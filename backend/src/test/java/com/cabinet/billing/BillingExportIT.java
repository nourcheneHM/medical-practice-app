package com.cabinet.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.support.BillingTestSupport;
import com.cabinet.support.Json;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** CSV export (approved plan §11). */
class BillingExportIT extends BillingTestSupport {

    private static final ZoneId TUNIS = ZoneId.of("Africa/Tunis");

    private List<String[]> csv(String type, LocalDate from, LocalDate to, String who) throws Exception {
        byte[] body = mvc.perform(authed(get("/api/v1/billing/export?type=" + type + "&from=" + from + "&to=" + to),
                        who)).andExpect(status().isOk())
                .andExpect(header().string("Content-Type", org.hamcrest.Matchers.startsWith("text/csv")))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("attachment")))
                .andReturn().getResponse().getContentAsByteArray();
        String text = new String(body, StandardCharsets.UTF_8);
        assertThat(text).startsWith("﻿");
        return Arrays.stream(text.substring(1).split("\r\n")).map(l -> l.split(";", -1)).toList();
    }

    @Test
    void paymentsCsvIdentifiesCorrectionsAndReconcilesWithInvoices() throws Exception {
        LocalDate today = LocalDate.now(TUNIS);
        Billed a = issued("100.000");
        Billed b = issued("60.000");
        String wrong = read(pay(a.invoiceId(), "CASH", "100.000").andReturn(), "$.id");
        mvc.perform(json(authed(post("/api/v1/payments/" + wrong + "/corrections"), admin),
                Json.of("reason", "Doublon"))).andExpect(status().isCreated());
        pay(a.invoiceId(), "CHEQUE", "40.000");
        pay(b.invoiceId(), "CASH", "60.000");
        List<String[]> rows = csv("PAYMENTS", today, today, admin);
        List<String> header = List.of(rows.getFirst());
        assertThat(header).contains("payment_status", "counted_amount", "patient_file_number")
                .doesNotContain("patient_name");
        int status = header.indexOf("payment_status");
        int counted = header.indexOf("counted_amount");
        int invoice = header.indexOf("invoice_number");
        String numberA = jdbc.queryForObject("SELECT number FROM invoice WHERE id = ?", String.class, a.invoiceId());
        String numberB = jdbc.queryForObject("SELECT number FROM invoice WHERE id = ?", String.class, b.invoiceId());
        List<String[]> mine = rows.stream().skip(1)
                .filter(r -> r[invoice].equals(numberA) || r[invoice].equals(numberB)).toList();
        assertThat(mine).hasSize(3);
        String[] corrected = mine.stream().filter(r -> r[0].equals(wrong)).findFirst().orElseThrow();
        assertThat(corrected[status]).isEqualTo("CORRECTED");
        assertThat(corrected[counted]).isEqualTo("0.000");
        assertThat(corrected[header.indexOf("amount_tnd")]).isEqualTo("100.000");
        BigDecimal countedSum = mine.stream().map(r -> new BigDecimal(r[counted])).reduce(BigDecimal.ZERO,
                BigDecimal::add);
        // equals the invoices' "paid" column
        List<String[]> invoices = csv("INVOICES", today, today, secretary);
        List<String> ih = List.of(invoices.getFirst());
        BigDecimal paid = invoices.stream().skip(1)
                .filter(r -> r[0].equals(numberA) || r[0].equals(numberB))
                .map(r -> new BigDecimal(r[ih.indexOf("paid")])).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(countedSum).isEqualByComparingTo(paid).isEqualByComparingTo("100.000");
        // no names anywhere, file numbers only
        String all = String.join("\n", rows.stream().map(r -> String.join(";", r)).toList())
                + String.join("\n", invoices.stream().map(r -> String.join(";", r)).toList());
        assertThat(all).doesNotContain(a.profile().getLastName()).doesNotContain(b.profile().getLastName())
                .contains(a.profile().getFileNumber()).doesNotContain("Doublon");
        assertThat(count("SELECT count(*) FROM billing_export_log WHERE period_from = ? AND type = 'PAYMENTS'",
                today)).isGreaterThanOrEqualTo(1);
        assertThat(count("SELECT count(*) FROM audit_log WHERE action = 'EXPORT' AND target_type = 'BILLING_EXPORT' "
                + "AND target_id IN (SELECT id FROM billing_export_log)")).isGreaterThanOrEqualTo(2);
    }

    @Test
    void referencesAreFormulaSafeAndThePeriodIsLimited() throws Exception {
        LocalDate today = LocalDate.now(TUNIS);
        Billed a = issued("10.000");
        pay(a.invoiceId(), java.util.UUID.randomUUID().toString(), "CHEQUE", "1.000", "=1+2");
        // references are not exported, but every cell goes through the escaping (checked in BillingUnitTest)
        assertThat(csv("PAYMENTS", today, today, secretary).stream().flatMap(Arrays::stream))
                .noneMatch(cell -> cell.startsWith("="));
        mvc.perform(authed(get("/api/v1/billing/export?type=PAYMENTS&from=" + today.minusDays(366) + "&to=" + today),
                admin)).andExpect(status().isBadRequest());
        mvc.perform(authed(get("/api/v1/billing/export?type=PAYMENTS&from=" + today + "&to=" + today.minusDays(1)),
                admin)).andExpect(status().isBadRequest());
    }
}
