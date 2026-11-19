package com.cabinet.billing.service;

import com.cabinet.audit.AuditAction;
import com.cabinet.audit.AuditService;
import com.cabinet.billing.api.BillingDtos.AlertView;
import com.cabinet.billing.api.BillingDtos.LedgerEntry;
import com.cabinet.billing.api.BillingDtos.PaymentView;
import com.cabinet.billing.domain.BillingEnums.InvoiceEventType;
import com.cabinet.billing.domain.BillingEnums.InvoiceStatus;
import com.cabinet.billing.domain.BillingEnums.PaymentMethod;
import com.cabinet.billing.domain.BillingEnums.PaymentStatus;
import com.cabinet.billing.domain.BillingRows.AlertRow;
import com.cabinet.billing.domain.BillingRows.InvoiceRow;
import com.cabinet.billing.domain.BillingRows.PaymentRow;
import com.cabinet.billing.domain.Money;
import com.cabinet.common.exception.ApiException;
import com.cabinet.common.exception.ErrorCode;
import com.cabinet.common.security.Role;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Billing administration (approved plan §4, §8, §9.8): payments ledger and alerts as financial metadata only (invoice
 * number, patient file number; never a patient name, appointment, doctor, line or document), admin corrections of desk
 * payments and admin resolution of alerts. Neither corrections nor resolutions move money or call Stripe.
 */
@Service
public class BillingAdminService {

    private final BillingStore store;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final ZoneId zone;

    public BillingAdminService(BillingStore store, AuditService audit, JdbcTemplate jdbc, Clock clock,
                               ZoneId practiceZone) {
        this.store = store;
        this.audit = audit;
        this.jdbc = jdbc;
        this.clock = clock;
        this.zone = practiceZone;
    }

    // ---------------------------------------------------------------- corrections (plan §8)

    @Transactional
    public PaymentView correct(UUID paymentId, String reason) {
        UUID by = BillingAccess.require(Role.ADMIN).id();
        PaymentRow found = store.findPayment(paymentId).orElseThrow(() -> ApiException.notFound("Payment"));
        InvoiceRow invoice = store.lockInvoice(found.invoiceId());
        PaymentRow payment = store.findPayment(paymentId).orElseThrow();
        if (!payment.method().isDesk()) {
            throw ApiException.conflict(ErrorCode.PAYMENT_NOT_CORRECTABLE,
                    "Online payments reflect money charged by Stripe and cannot be corrected here.");
        }
        if (payment.corrected()) {
            throw ApiException.conflict(ErrorCode.PAYMENT_NOT_CORRECTABLE, "This payment is already corrected.");
        }
        Instant now = clock.instant();
        UUID correctionId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO payment_correction (id, payment_id, invoice_id, reason, corrected_by, corrected_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """, correctionId, paymentId, invoice.id(), reason.strip(), by, Timestamp.from(now));
        boolean reopened = invoice.status() == InvoiceStatus.PAID;
        jdbc.update("""
                UPDATE invoice SET paid_total = paid_total - ?, status = ?, updated_at = ?, updated_by = ?,
                       version = version + 1
                 WHERE id = ?
                """, payment.amount(), reopened ? InvoiceStatus.ISSUED.name() : invoice.status().name(),
                Timestamp.from(now), by, invoice.id());
        store.event(invoice.id(), InvoiceEventType.PAYMENT_CORRECTED, by, paymentId, now);
        if (reopened) {
            store.event(invoice.id(), InvoiceEventType.REOPENED_BY_CORRECTION, by, paymentId, now);
        }
        audit.record(AuditAction.CORRECT_PAYMENT, "PAYMENT_CORRECTION", correctionId);
        return BillingViews.payment(store.findPayment(paymentId).orElseThrow());
    }

    // ---------------------------------------------------------------- alerts (plan §9.8)

    /** Admin resolution with a mandatory note. Never credits anything: the disputed payment stays uncredited. */
    @Transactional
    public AlertView resolve(UUID alertId, String note) {
        UUID by = BillingAccess.require(Role.ADMIN).id();
        AlertRow found = store.findAlert(alertId).orElseThrow(() -> ApiException.notFound("Alert"));
        Instant now = clock.instant();
        if (found.invoiceId() != null) {
            store.lockInvoice(found.invoiceId());   // lock order: invoice -> alert
        }
        AlertRow alert = jdbc.query("SELECT id, type, invoice_id, attempt_id, event_id, created_at, resolved_by, "
                + "resolved_at, resolution_note FROM billing_alert WHERE id = ? FOR UPDATE", BillingStore.ALERT, alertId)
                .getFirst();
        if (alert.resolved()) {
            throw ApiException.conflict(ErrorCode.ALERT_ALREADY_RESOLVED, "This alert is already resolved.");
        }
        jdbc.update("UPDATE billing_alert SET resolved_by = ?, resolved_at = ?, resolution_note = ? WHERE id = ?",
                by, Timestamp.from(now), note.strip(), alertId);
        if (alert.invoiceId() != null) {
            if (!store.hasUnresolvedAlert(alert.invoiceId())) {
                jdbc.update("UPDATE invoice SET alert_flag = FALSE, updated_at = ? WHERE id = ?",
                        Timestamp.from(now), alert.invoiceId());
            }
            store.event(alert.invoiceId(), InvoiceEventType.ALERT_RESOLVED, by, alertId, now);
        }
        audit.record(AuditAction.RESOLVE_ALERT, "BILLING_ALERT", alertId);
        return alertView(store.findAlert(alertId).orElseThrow());
    }

    @Transactional(readOnly = true)
    public List<AlertView> alerts(Boolean resolved) {
        BillingAccess.require(Role.SECRETARY, Role.ADMIN);
        String where = resolved == null ? "" : resolved ? " WHERE resolved_at IS NOT NULL" : " WHERE resolved_at IS NULL";
        return jdbc.query("SELECT id, type, invoice_id, attempt_id, event_id, created_at, resolved_by, resolved_at, "
                        + "resolution_note FROM billing_alert" + where + " ORDER BY created_at DESC LIMIT 500",
                BillingStore.ALERT).stream().map(this::alertView).toList();
    }

    AlertView alertView(AlertRow a) {
        InvoiceRow invoice = a.invoiceId() == null ? null : store.findInvoice(a.invoiceId()).orElse(null);
        return BillingViews.alert(a, invoice == null ? null : invoice.number(),
                invoice == null ? null : invoice.patientFileNumber(),
                a.attemptId() == null ? null : store.findAttempt(a.attemptId()).orElse(null));
    }

    // ---------------------------------------------------------------- payments ledger (admin)

    @Transactional(readOnly = true)
    public Page<LedgerEntry> ledger(String invoiceNumber, LocalDate from, LocalDate to, PaymentMethod method,
                                    PaymentStatus status, int page, int size) {
        BillingAccess.require(Role.ADMIN);
        StringBuilder where = new StringBuilder(" WHERE TRUE");
        List<Object> args = new ArrayList<>();
        if (invoiceNumber != null && !invoiceNumber.isBlank()) {
            where.append(" AND i.number = ?");
            args.add(invoiceNumber.strip());
        }
        if (from != null) {
            where.append(" AND p.paid_at >= ?");
            args.add(Timestamp.from(from.atStartOfDay(zone).toInstant()));
        }
        if (to != null) {
            where.append(" AND p.paid_at < ?");
            args.add(Timestamp.from(to.plusDays(1).atStartOfDay(zone).toInstant()));
        }
        if (method != null) {
            where.append(" AND p.method = ?");
            args.add(method.name());
        }
        if (status != null) {
            where.append(status == PaymentStatus.CORRECTED ? " AND c.id IS NOT NULL" : " AND c.id IS NULL");
        }
        String from_ = " FROM payment p JOIN invoice i ON i.id = p.invoice_id"
                + " LEFT JOIN payment_correction c ON c.payment_id = p.id";
        long total = jdbc.queryForObject("SELECT count(*)" + from_ + where, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(size);
        pageArgs.add((long) page * size);
        List<LedgerEntry> rows = jdbc.query("SELECT " + BillingStore.PAYMENT_COLUMNS
                        + ", i.number AS invoice_number, i.patient_file_number" + from_ + where
                        + " ORDER BY p.paid_at DESC, p.id DESC LIMIT ? OFFSET ?",
                (rs, i) -> {
                    PaymentRow p = BillingStore.PAYMENT.mapRow(rs, i);
                    return new LedgerEntry(p.id(), p.invoiceId(), rs.getString("invoice_number"),
                            rs.getString("patient_file_number"), p.paidAt(), p.method(), Money.formatTnd(p.amount()),
                            Money.TND, p.providerAmount() == null ? null : Money.formatUsd(p.providerAmount()),
                            p.providerCurrency(), p.conversionRule(), p.reference(), BillingViews.status(p),
                            p.stripeSessionId(), p.stripePaymentIntentId(), BillingViews.correction(p));
                }, pageArgs.toArray());
        return new PageImpl<>(rows, PageRequest.of(page, size), total);
    }
}
