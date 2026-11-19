package com.cabinet.billing.service;

import com.cabinet.audit.AuditAction;
import com.cabinet.audit.AuditService;
import com.cabinet.billing.domain.BillingEnums.ExportType;
import com.cabinet.billing.domain.BillingRows.InvoiceRow;
import com.cabinet.billing.domain.BillingRows.PaymentRow;
import com.cabinet.billing.domain.Money;
import com.cabinet.common.exception.ApiException;
import com.cabinet.common.security.Role;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * CSV export for the accountant (approved plan §11): patient file number only (no names, contact details or medical
 * data), all amounts positive, corrected payments identifiable ({@code payment_status}, {@code counted_amount}),
 * protected against spreadsheet formula injection. Every export is logged ({@code billing_export_log}) and audited.
 */
@Service
public class BillingExportService {

    static final int MAX_DAYS = 366;
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final ZoneId zone;

    public BillingExportService(AuditService audit, JdbcTemplate jdbc, Clock clock, ZoneId practiceZone) {
        this.audit = audit;
        this.jdbc = jdbc;
        this.clock = clock;
        this.zone = practiceZone;
    }

    public record Csv(String filename, byte[] content) {
    }

    @Transactional
    public Csv export(ExportType type, LocalDate from, LocalDate to) {
        UUID by = BillingAccess.require(Role.SECRETARY, Role.ADMIN).id();
        if (to.isBefore(from)) {
            throw ApiException.fieldError("to", "must not be before from");
        }
        if (ChronoUnit.DAYS.between(from, to) + 1 > MAX_DAYS) {
            throw ApiException.fieldError("to", "the period must not exceed " + MAX_DAYS + " days");
        }
        Timestamp start = Timestamp.from(from.atStartOfDay(zone).toInstant());
        Timestamp end = Timestamp.from(to.plusDays(1).atStartOfDay(zone).toInstant());
        StringBuilder csv = new StringBuilder("﻿");
        int rows = type == ExportType.INVOICES ? invoices(csv, start, end) : payments(csv, start, end);
        UUID logId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO billing_export_log (id, exported_by, exported_at, type, period_from, period_to, row_count)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, logId, by, Timestamp.from(clock.instant()), type.name(), from, to, rows);
        audit.record(AuditAction.EXPORT, "BILLING_EXPORT", logId);
        String name = (type == ExportType.INVOICES ? "factures" : "paiements") + "-" + from + "-" + to + ".csv";
        return new Csv(name, csv.toString().getBytes(StandardCharsets.UTF_8));
    }

    private int invoices(StringBuilder csv, Timestamp start, Timestamp end) {
        row(csv, "invoice_number", "status", "issue_date", "service_date", "patient_file_number", "total", "paid",
                "balance", "cancelled_date", "alert_flag");
        List<InvoiceRow> invoices = jdbc.query("SELECT " + BillingStore.INVOICE_COLUMNS
                        + " FROM invoice i WHERE i.number IS NOT NULL AND i.issued_at >= ? AND i.issued_at < ?"
                        + " ORDER BY i.issued_at, i.number",
                BillingStore.INVOICE, start, end);
        for (InvoiceRow i : invoices) {
            row(csv, i.number(), i.status().name(), date(i.issuedAt()), i.serviceDate().toString(),
                    i.patientFileNumber(), Money.formatTnd(i.total()), Money.formatTnd(i.paidTotal()),
                    Money.formatTnd(i.balance()), date(i.cancelledAt()), String.valueOf(i.alertFlag()));
        }
        return invoices.size();
    }

    private int payments(StringBuilder csv, Timestamp start, Timestamp end) {
        row(csv, "payment_id", "invoice_number", "patient_file_number", "payment_date", "method", "amount_tnd",
                "payment_status", "counted_amount", "correction_date", "correction_id", "amount_usd",
                "provider_currency", "conversion_rule", "stripe_checkout_session_id", "stripe_payment_intent_id");
        List<Object[]> lines = jdbc.query("SELECT " + BillingStore.PAYMENT_COLUMNS
                        + ", i.number AS invoice_number, i.patient_file_number"
                        + " FROM payment p JOIN invoice i ON i.id = p.invoice_id"
                        + " LEFT JOIN payment_correction c ON c.payment_id = p.id"
                        + " WHERE p.paid_at >= ? AND p.paid_at < ? ORDER BY p.paid_at, p.id",
                (rs, n) -> new Object[] {BillingStore.PAYMENT.mapRow(rs, n), rs.getString("invoice_number"),
                        rs.getString("patient_file_number")}, start, end);
        for (Object[] line : lines) {
            PaymentRow p = (PaymentRow) line[0];
            row(csv, p.id().toString(), (String) line[1], (String) line[2], dateTime(p.paidAt()), p.method().name(),
                    Money.formatTnd(p.amount()), BillingViews.status(p).name(),
                    Money.formatTnd(p.corrected() ? 0 : p.amount()), date(p.correctedAt()),
                    p.correctionId() == null ? "" : p.correctionId().toString(),
                    p.providerAmount() == null ? "" : Money.formatUsd(p.providerAmount()), p.providerCurrency(),
                    p.conversionRule(), p.stripeSessionId(), p.stripePaymentIntentId());
        }
        return lines.size();
    }

    private String date(Instant instant) {
        return instant == null ? "" : instant.atZone(zone).toLocalDate().toString();
    }

    private String dateTime(Instant instant) {
        return DATE_TIME.format(instant.atZone(zone));
    }

    private static void row(StringBuilder csv, String... cells) {
        for (int i = 0; i < cells.length; i++) {
            if (i > 0) {
                csv.append(';');
            }
            csv.append(cell(cells[i]));
        }
        csv.append("\r\n");
    }

    /** RFC 4180 quoting; a cell a spreadsheet would read as a formula is prefixed with an apostrophe. */
    static String cell(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        String safe = value;
        char first = value.charAt(0);
        if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
            safe = "'" + value;
        }
        if (safe.contains(";") || safe.contains("\"") || safe.contains("\n") || safe.contains("\r")) {
            return "\"" + safe.replace("\"", "\"\"") + "\"";
        }
        return safe;
    }
}
