package com.cabinet.billing.service;

import com.cabinet.audit.AuditAction;
import com.cabinet.audit.AuditService;
import com.cabinet.billing.api.BillingDtos.LineRequest;
import com.cabinet.billing.domain.BillingEnums.InvoiceEventType;
import com.cabinet.billing.domain.BillingEnums.InvoiceStatus;
import com.cabinet.billing.domain.BillingRows.InvoiceRow;
import com.cabinet.billing.domain.Money;
import com.cabinet.billing.service.BillingItemService.ItemRow;
import com.cabinet.common.exception.ApiException;
import com.cabinet.common.exception.ErrorCode;
import com.cabinet.common.security.Role;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Invoice lifecycle for secretaries (approved plan §6): one invoice per completed appointment, draft lines replaced as
 * a whole, issue with a gapless yearly number and an issue-time snapshot, cancellation while nothing is paid. Issued
 * content is immutable (also enforced by triggers, V22).
 */
@Service
public class InvoiceService {

    static final String AUDIT_TARGET = "INVOICE";

    private final BillingStore store;
    private final BillingItemService items;
    private final CheckoutService checkout;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final ZoneId zone;

    public InvoiceService(BillingStore store, BillingItemService items, CheckoutService checkout, AuditService audit,
                          JdbcTemplate jdbc, TransactionTemplate tx, Clock clock, ZoneId practiceZone) {
        this.store = store;
        this.items = items;
        this.checkout = checkout;
        this.audit = audit;
        this.jdbc = jdbc;
        this.tx = tx;
        this.clock = clock;
        this.zone = practiceZone;
    }

    private record NewLine(UUID itemId, String label, int quantity, long unitPrice) {
        long total() {
            return Math.multiplyExact(unitPrice, (long) quantity);
        }
    }

    // ---------------------------------------------------------------- drafts

    @Transactional
    public UUID createDraft(UUID appointmentId, List<LineRequest> lineRequests) {
        UUID by = BillingAccess.require(Role.SECRETARY).id();
        Map<String, Object> appointment;
        try {
            appointment = jdbc.queryForMap(
                    "SELECT patient_id, doctor_id, start_at, status FROM appointment WHERE id = ?", appointmentId);
        } catch (EmptyResultDataAccessException e) {
            throw ApiException.notFound("Appointment");
        }
        if (!"TERMINE".equals(appointment.get("status"))) {
            throw ApiException.conflict(ErrorCode.APPOINTMENT_NOT_BILLABLE,
                    "Only a completed appointment (TERMINE) can be invoiced.");
        }
        if (Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM invoice WHERE appointment_id = ? AND status <> 'CANCELLED')",
                Boolean.class, appointmentId))) {
            throw ApiException.conflict(ErrorCode.INVOICE_ALREADY_EXISTS, "This appointment already has an invoice.");
        }
        List<NewLine> lines = resolveLines(lineRequests == null ? List.of() : lineRequests);
        UUID id = UUID.randomUUID();
        Instant now = clock.instant();
        LocalDate serviceDate = ((Timestamp) appointment.get("start_at")).toInstant().atZone(zone).toLocalDate();
        jdbc.update("""
                INSERT INTO invoice (id, patient_id, appointment_id, doctor_id, service_date, currency, status, total,
                                     created_at, created_by, updated_at, updated_by)
                VALUES (?, ?, ?, ?, ?, 'TND', 'DRAFT', ?, ?, ?, ?, ?)
                """, id, appointment.get("patient_id"), appointmentId, appointment.get("doctor_id"), serviceDate,
                sum(lines), ts(now), by, ts(now), by);
        insertLines(id, lines);
        store.event(id, InvoiceEventType.CREATED, by, null, now);
        return id;
    }

    /** Replaces all lines of a draft (the invoice row is locked and must be DRAFT). */
    @Transactional
    public void replaceLines(UUID invoiceId, List<LineRequest> lineRequests) {
        UUID by = BillingAccess.require(Role.SECRETARY).id();
        List<NewLine> lines = resolveLines(lineRequests);
        InvoiceRow invoice = store.lockInvoice(invoiceId);
        if (invoice.status() != InvoiceStatus.DRAFT) {
            throw ApiException.conflict(ErrorCode.INVOICE_NOT_EDITABLE, "Only a draft invoice can be changed.");
        }
        Instant now = clock.instant();
        jdbc.update("DELETE FROM invoice_line WHERE invoice_id = ?", invoiceId);
        insertLines(invoiceId, lines);
        jdbc.update("""
                UPDATE invoice SET total = ?, updated_at = ?, updated_by = ?, version = version + 1 WHERE id = ?
                """, sum(lines), ts(now), by, invoiceId);
        store.event(invoiceId, InvoiceEventType.LINES_REPLACED, by, null, now);
    }

    /** Label and price are copied from the price list (price snapshot); a draft price may be adjusted. */
    private List<NewLine> resolveLines(List<LineRequest> requests) {
        List<NewLine> lines = new ArrayList<>();
        Map<UUID, ItemRow> cache = new HashMap<>();
        for (int i = 0; i < requests.size(); i++) {
            LineRequest r = requests.get(i);
            ItemRow item = cache.computeIfAbsent(r.itemId(), id -> items.find(id).orElse(null));
            if (item == null || !item.active()) {
                throw ApiException.fieldError("lines[" + i + "].itemId", "unknown or inactive billing item");
            }
            long price = r.unitPrice() == null ? item.unitPrice()
                    : Money.parseTnd(r.unitPrice(), "lines[" + i + "].unitPrice");
            lines.add(new NewLine(item.id(), item.label(), r.quantity(), price));
        }
        return lines;
    }

    private void insertLines(UUID invoiceId, List<NewLine> lines) {
        for (int i = 0; i < lines.size(); i++) {
            NewLine l = lines.get(i);
            jdbc.update("""
                    INSERT INTO invoice_line (id, invoice_id, position, item_id, label, quantity, unit_price, line_total)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """, UUID.randomUUID(), invoiceId, i + 1, l.itemId(), l.label(), l.quantity(), l.unitPrice(),
                    l.total());
        }
    }

    private static long sum(List<NewLine> lines) {
        return lines.stream().mapToLong(NewLine::total).reduce(0L, Math::addExact);
    }

    // ---------------------------------------------------------------- issue (plan §6.3)

    @Transactional
    public void issue(UUID invoiceId) {
        UUID by = BillingAccess.require(Role.SECRETARY).id();
        InvoiceRow invoice = store.lockInvoice(invoiceId);
        if (invoice.status() != InvoiceStatus.DRAFT) {
            throw ApiException.conflict(ErrorCode.INVALID_INVOICE_STATUS, "Only a draft invoice can be issued.");
        }
        if (store.lines(invoiceId).isEmpty() || invoice.total() <= 0) {
            throw ApiException.fieldError("lines", "at least one line is required to issue the invoice");
        }
        Instant now = clock.instant();
        Map<String, Object> patient = jdbc.queryForMap(
                "SELECT file_number, first_name, last_name FROM patient WHERE id = ?", invoice.patientId());
        Map<String, Object> doctor = jdbc.queryForMap(
                "SELECT first_name, last_name FROM users WHERE id = ?", invoice.doctorId());
        Map<String, String> settings = new HashMap<>();
        jdbc.query("SELECT key, value FROM system_setting", rs -> {
            settings.put(rs.getString("key"), rs.getString("value"));
        });
        int year = now.atZone(zone).getYear();
        // lock order: invoice (held) -> counter row of the year, locked until commit (gapless, unique)
        Integer next = jdbc.queryForObject("""
                INSERT INTO invoice_number_counter (year, last_value) VALUES (?, 1)
                ON CONFLICT (year) DO UPDATE SET last_value = invoice_number_counter.last_value + 1
                RETURNING last_value
                """, Integer.class, year);
        String number = "F-" + year + "-" + (next < 1_000_000 ? String.format("%06d", next) : next.toString());
        jdbc.update("""
                UPDATE invoice SET status = 'ISSUED', number = ?, issued_at = ?,
                       patient_name = ?, patient_file_number = ?, doctor_name = ?, practice_name = ?,
                       practice_address = ?, practice_phone = ?, practice_tax_id = ?, invoice_footer = ?,
                       updated_at = ?, updated_by = ?, version = version + 1
                 WHERE id = ?
                """, number, ts(now),
                patient.get("first_name") + " " + patient.get("last_name"), patient.get("file_number"),
                doctor.get("first_name") + " " + doctor.get("last_name"), settings.get("practice_name"),
                settings.get("practice_address"), settings.get("practice_phone"), settings.get("practice_tax_id"),
                settings.get("invoice_footer"), ts(now), by, invoiceId);
        store.event(invoiceId, InvoiceEventType.ISSUED, by, null, now);
        audit.record(AuditAction.ISSUE, AUDIT_TARGET, invoiceId);
    }

    // ---------------------------------------------------------------- cancel (plan §6.2)

    /**
     * Discards a draft, or cancels an issued invoice that received no payment. Online attempts are closed first
     * (Stripe calls outside any transaction); an unresolved payment alert blocks the cancellation.
     */
    public void cancel(UUID invoiceId, String reason) {
        UUID by = BillingAccess.require(Role.SECRETARY).id();
        InvoiceRow current = store.requireInvoice(invoiceId);
        checkCancellable(current);
        if (current.status() == InvoiceStatus.ISSUED) {
            checkout.closeAllAttempts(invoiceId);
        }
        tx.executeWithoutResult(status -> {
            InvoiceRow invoice = store.lockInvoice(invoiceId);
            checkCancellable(invoice);
            if (store.nonFinalAttempt(invoiceId).isPresent()) {
                throw CheckoutService.inProgress(CheckoutService.RETRY_CONFLICT_SECONDS);
            }
            Instant now = clock.instant();
            jdbc.update("""
                    UPDATE invoice SET status = 'CANCELLED', cancelled_at = ?, cancelled_by = ?, cancel_reason = ?,
                           updated_at = ?, updated_by = ?, version = version + 1
                     WHERE id = ?
                    """, ts(now), by, reason.strip(), ts(now), by, invoiceId);
            store.event(invoiceId, InvoiceEventType.CANCELLED, by, null, now);
            audit.record(AuditAction.CANCEL, AUDIT_TARGET, invoiceId);
        });
    }

    private static void checkCancellable(InvoiceRow invoice) {
        switch (invoice.status()) {
            case DRAFT -> {
            }
            case ISSUED -> {
                if (invoice.alertFlag()) {
                    throw CheckoutService.alertUnresolved();
                }
                if (invoice.paidTotal() > 0) {
                    throw ApiException.conflict(ErrorCode.INVOICE_HAS_PAYMENTS,
                            "An invoice that received a payment cannot be cancelled.");
                }
            }
            case PAID -> throw ApiException.conflict(ErrorCode.INVOICE_HAS_PAYMENTS,
                    "An invoice that received a payment cannot be cancelled.");
            case CANCELLED -> throw ApiException.conflict(ErrorCode.INVALID_INVOICE_STATUS,
                    "This invoice is already cancelled.");
        }
    }

    private static Timestamp ts(Instant instant) {
        return Timestamp.from(instant);
    }
}
