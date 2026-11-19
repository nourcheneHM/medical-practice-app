package com.cabinet.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.patient.domain.Patient;
import com.cabinet.support.BillingTestSupport;
import com.cabinet.support.Json;
import java.time.Year;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

/** Invoices (approved plan §5, §6, §10): drafts, price snapshots, gapless numbering, immutability, cancellation, PDF. */
class InvoiceLifecycleIT extends BillingTestSupport {

    @Test
    void draftFromCompletedAppointmentWithPriceSnapshot() throws Exception {
        Patient patient = patientProfile();
        UUID consult = item("Consultation", "60.000");
        UUID ecg = item("ECG", "25.500");
        UUID appointment = completedAppointment(patient);
        createDraft(appointment, "[" + line(consult, 1) + "," + line(ecg, 2, "20.250") + "]")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.number").doesNotExist())
                .andExpect(jsonPath("$.total").value("100.500"))
                .andExpect(jsonPath("$.lines[1].unitPrice").value("20.250"))
                .andExpect(jsonPath("$.lines[1].lineTotal").value("40.500"))
                .andExpect(jsonPath("$.currency").value("TND"));
        // one non-cancelled invoice per appointment
        createDraft(appointment, "[]").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVOICE_ALREADY_EXISTS"));
    }

    @Test
    void onlyCompletedAppointmentsAreBillable() throws Exception {
        Patient patient = patientProfile();
        for (String s : List.of("CONFIRME", "ANNULE", "ABSENT")) {
            createDraft(appointmentWithStatus(patient, s), "[]").andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("APPOINTMENT_NOT_BILLABLE"));
        }
        createDraft(UUID.randomUUID(), "[]").andExpect(status().isNotFound());
    }

    @Test
    void priceListChangesNeverAlterExistingLines() throws Exception {
        UUID item = item("Consultation", "60.000");
        UUID invoice = draft(completedAppointment(patientProfile()), "[" + line(item, 1) + "]");
        issue(invoice).andExpect(status().isOk());
        mvc.perform(json(authed(put("/api/v1/billing/items/" + item), admin),
                Json.of("label", "Consultation longue", "unitPrice", "80.000"))).andExpect(status().isOk());
        mvc.perform(authed(get("/api/v1/invoices/" + invoice), secretary))
                .andExpect(jsonPath("$.lines[0].label").value("Consultation"))
                .andExpect(jsonPath("$.lines[0].unitPrice").value("60.000"))
                .andExpect(jsonPath("$.total").value("60.000"));
    }

    @Test
    void draftLinesAreReplacedAsAWholeUntilIssued() throws Exception {
        UUID a = item("A", "10.000");
        UUID b = item("B", "5.000");
        UUID invoice = draft(completedAppointment(patientProfile()), "[" + line(a, 1) + "]");
        mvc.perform(authed(put("/api/v1/invoices/" + invoice), secretary).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lines\":[" + line(b, 3) + "," + line(a, 2) + "]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines.length()").value(2))
                .andExpect(jsonPath("$.total").value("35.000"));
        // issuing needs a line
        UUID empty = draft(completedAppointment(patientProfile()), "[]");
        issue(empty).andExpect(status().isBadRequest());
        issue(invoice).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ISSUED"));
        mvc.perform(authed(put("/api/v1/invoices/" + invoice), secretary).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lines\":[" + line(a, 1) + "]}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVOICE_NOT_EDITABLE"));
        issue(invoice).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVALID_INVOICE_STATUS"));
    }

    @Test
    void numbersAreGaplessAndUniqueUnderConcurrentIssues() throws Exception {
        UUID item = item("Consultation", "60.000");
        List<UUID> drafts = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            drafts.add(draft(completedAppointment(patientProfile()), "[" + line(item, 1) + "]"));
        }
        // a discarded draft never takes a number
        UUID discarded = draft(completedAppointment(patientProfile()), "[" + line(item, 1) + "]");
        cancel(discarded).andExpect(status().isOk()).andExpect(jsonPath("$.number").doesNotExist());
        int year = Year.now(ZoneId.of("Africa/Tunis")).getValue();
        Integer before = jdbc.query("SELECT last_value FROM invoice_number_counter WHERE year = ?",
                rs -> rs.next() ? rs.getInt(1) : 0, year);
        ExecutorService pool = Executors.newFixedThreadPool(6);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<MvcResult>> results = new ArrayList<>();
        for (UUID d : drafts) {
            results.add(pool.submit(() -> {
                go.await();
                return issue(d).andReturn();
            }));
        }
        go.countDown();
        Set<String> numbers = new HashSet<>();
        for (Future<MvcResult> f : results) {
            MvcResult r = f.get(30, TimeUnit.SECONDS);
            assertThat(r.getResponse().getStatus()).isEqualTo(200);
            numbers.add(read(r, "$.number"));
        }
        pool.shutdown();
        Set<String> expected = new HashSet<>();
        for (int n = before + 1; n <= before + 6; n++) {
            expected.add("F-" + year + "-" + String.format("%06d", n));
        }
        assertThat(numbers).isEqualTo(expected);
    }

    @Test
    void cancellationRules() throws Exception {
        Billed b = issued("80.000");
        // a cancelled issued invoice keeps its number and stays visible to the patient
        String number = jdbc.queryForObject("SELECT number FROM invoice WHERE id = ?", String.class, b.invoiceId());
        cancel(b.invoiceId()).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.number").value(number))
                .andExpect(jsonPath("$.cancelReason").value("Erreur de saisie"));
        cancel(b.invoiceId()).andExpect(status().isConflict());
        patientView(b).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.onlinePaymentAvailable").value(false));
        // the appointment can be invoiced again
        UUID appointment = jdbc.queryForObject("SELECT appointment_id FROM invoice WHERE id = ?", UUID.class,
                b.invoiceId());
        createDraft(appointment, "[]").andExpect(status().isCreated());
        // no cancellation once a payment is received
        Billed paid = issued("80.000");
        pay(paid.invoiceId(), "CASH", "10.000").andExpect(status().isCreated());
        cancel(paid.invoiceId()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVOICE_HAS_PAYMENTS"));
        mvc.perform(json(authed(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/invoices/" + paid.invoiceId() + "/cancel"), secretary), Json.of("reason", " ")))
                .andExpect(status().isBadRequest());
        assertThat(count("SELECT count(*) FROM audit_log WHERE action = 'CANCEL' AND target_id = ?", b.invoiceId()))
                .isEqualTo(1);
        assertThat(count("SELECT count(*) FROM audit_log WHERE action = 'ISSUE' AND target_id = ? "
                + "AND patient_id IS NULL", b.invoiceId())).isEqualTo(1);
    }

    @Test
    void issueSnapshotIsFrozenAndUsedByThePdf() throws Exception {
        mvc.perform(json(authed(put("/api/v1/settings"), admin), Json.of("practiceName", "Cabinet Avant",
                "practiceAddress", "1 rue", "practicePhone", null, "practiceTaxId", "TAX-OLD",
                "invoiceFooter", null))).andExpect(status().isOk());
        Billed b = issued("120.000");
        mvc.perform(json(authed(put("/api/v1/settings"), admin), Json.of("practiceName", "Cabinet Après",
                "practiceAddress", "2 avenue", "practicePhone", "+216 70 000 000", "practiceTaxId", "TAX-NEW",
                "invoiceFooter", "Merci"))).andExpect(status().isOk());
        String text = pdfText(mvc.perform(authed(get("/api/v1/invoices/" + b.invoiceId() + "/pdf"), secretary))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/pdf"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("attachment")))
                .andReturn().getResponse().getContentAsByteArray());
        assertThat(text).contains("FACTURE N° F-").contains("120,000 TND").contains("Consultation")
                .contains(b.profile().getFileNumber()).contains("Cabinet Avant").contains("TAX-OLD")
                .doesNotContain("TAX-NEW").doesNotContain("Cabinet Après")
                .doesNotContain("USD");
        // issued after the change: the new values are printed
        Billed later = issued("50.000");
        String laterText = pdfText(mvc.perform(authed(get("/api/v1/invoices/" + later.invoiceId() + "/pdf"),
                secretary)).andReturn().getResponse().getContentAsByteArray());
        assertThat(laterText).contains("Cabinet Après").contains("Identifiant fiscal : TAX-NEW").contains("Merci");
    }

    @Test
    void invoicePdfIsIdenticalBeforeAndAfterPaymentsAndReceiptShowsBalance() throws Exception {
        Billed b = issued("120.000");
        byte[] before = mvc.perform(authed(get("/api/v1/invoices/" + b.invoiceId() + "/pdf"), secretary))
                .andReturn().getResponse().getContentAsByteArray();
        String paymentId = read(pay(b.invoiceId(), "CHEQUE", "70.000").andReturn(), "$.id");
        pay(b.invoiceId(), "CASH", "50.000").andExpect(status().isCreated());
        assertThat(invoiceStatus(b.invoiceId())).isEqualTo("PAID");
        byte[] after = mvc.perform(authed(get("/api/v1/invoices/" + b.invoiceId() + "/pdf"), secretary))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(after).isEqualTo(before);
        String receipt = pdfText(mvc.perform(authed(get("/api/v1/payments/" + paymentId + "/receipt"), secretary))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        assertThat(receipt).contains("REÇU DE PAIEMENT").contains("70,000 TND").contains("Chèque")
                .contains("Reste à payer après ce paiement : 50,000 TND");
        // drafts carry a watermark
        UUID draft = draft(completedAppointment(patientProfile()), "[" + line(item("X", "1.000"), 1) + "]");
        assertThat(pdfText(mvc.perform(authed(get("/api/v1/invoices/" + draft + "/pdf"), secretary))
                .andReturn().getResponse().getContentAsByteArray())).contains("BROUILLON");
    }

    @Test
    void patientsSeeOnlyTheirIssuedInvoices() throws Exception {
        Billed mine = issued("30.000");
        Billed other = issued("30.000");
        UUID myDraft = draft(completedAppointment(mine.profile()), "[]");
        mvc.perform(authed(get("/api/v1/patients/me/invoices"), mine.patient())).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(mine.invoiceId().toString()));
        mvc.perform(authed(get("/api/v1/patients/me/invoices/" + other.invoiceId()), mine.patient()))
                .andExpect(status().isNotFound());
        mvc.perform(authed(get("/api/v1/patients/me/invoices/" + myDraft), mine.patient()))
                .andExpect(status().isNotFound());
        mvc.perform(authed(get("/api/v1/patients/me/invoices/" + other.invoiceId() + "/pdf"), mine.patient()))
                .andExpect(status().isNotFound());
        String otherPayment = read(pay(other.invoiceId(), "CASH", "5.000").andReturn(), "$.id");
        mvc.perform(authed(get("/api/v1/patients/me/payments/" + otherPayment + "/receipt"), mine.patient()))
                .andExpect(status().isNotFound());
        String text = pdfText(mvc.perform(authed(get("/api/v1/patients/me/invoices/" + mine.invoiceId() + "/pdf"),
                mine.patient())).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        assertThat(text).contains("30,000 TND");
        patientView(mine).andExpect(jsonPath("$.total").value("30.000"))
                .andExpect(jsonPath("$.currency").value("TND"))
                .andExpect(jsonPath("$.onlinePaymentAvailable").value(true))
                .andExpect(jsonPath("$.paymentInProgress").value(false));
    }

    static String pdfText(byte[] pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(doc);
        }
    }
}
