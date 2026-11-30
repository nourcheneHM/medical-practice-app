package com.cabinet.billing.service;

import com.cabinet.billing.domain.BillingEnums.AlertType;
import com.cabinet.billing.domain.BillingEnums.AttemptStatus;
import com.cabinet.billing.domain.BillingEnums.ClosedBy;
import com.cabinet.billing.domain.BillingEnums.InvoiceEventType;
import com.cabinet.billing.domain.BillingEnums.InvoiceStatus;
import com.cabinet.billing.domain.BillingEnums.PaymentMethod;
import com.cabinet.billing.domain.BillingRows.AlertRow;
import com.cabinet.billing.domain.BillingRows.AttemptRow;
import com.cabinet.billing.domain.BillingRows.InvoiceRow;
import com.cabinet.billing.domain.BillingRows.LineRow;
import com.cabinet.billing.domain.BillingRows.PaymentRow;
import com.cabinet.common.exception.ApiException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * SQL access to the billing tables. Locking methods ({@code lock…}, {@code FOR UPDATE}) require the caller's
 * transaction and must be called in the global lock order of plan §17: webhook event, invoice, checkout attempt(s),
 * then new rows, then the number counter.
 */
@Component
public class BillingStore {

    static final String INVOICE_COLUMNS = """
            i.id, i.patient_id, i.appointment_id, i.doctor_id, i.service_date, i.currency, i.status, i.number,
            i.issued_at, i.total, i.paid_total, i.alert_flag, i.cancelled_at, i.cancelled_by, i.cancel_reason,
            i.patient_name, i.patient_file_number, i.doctor_name, i.practice_name, i.practice_address,
            i.practice_phone, i.practice_tax_id, i.invoice_footer, i.created_at, i.created_by, i.updated_at, i.stamp_id
            """;

    static final String PAYMENT_COLUMNS = """
            p.id, p.invoice_id, p.method, p.amount, p.paid_at, p.reference, p.balance_after, p.recorded_by,
            p.client_request_id, p.provider_amount, p.provider_currency, p.conversion_rule, p.stripe_session_id,
            p.stripe_payment_intent_id, p.checkout_attempt_id, p.created_at, p.stamp_id,
            c.id AS correction_id, c.corrected_at, c.corrected_by, c.reason AS correction_reason
            """;

    private static final String ATTEMPT_COLUMNS = """
            id, invoice_id, status, expected_amount, expected_provider_amount, created_at, send_deadline, expires_at,
            sends_started, sends_answered, all_answers_rejected, last_send_outcome, stripe_session_id,
            stripe_created_at, checkout_url, credited, closed_by, updated_at
            """;

    private static final String ALERT_COLUMNS = """
            id, type, invoice_id, attempt_id, event_id, created_at, resolved_by, resolved_at, resolution_note
            """;

    static final RowMapper<InvoiceRow> INVOICE = (rs, i) -> new InvoiceRow(
            rs.getObject("id", UUID.class), rs.getObject("patient_id", UUID.class),
            rs.getObject("appointment_id", UUID.class), rs.getObject("doctor_id", UUID.class),
            rs.getObject("service_date", java.time.LocalDate.class), rs.getString("currency"),
            InvoiceStatus.valueOf(rs.getString("status")), rs.getString("number"), instant(rs, "issued_at"),
            rs.getLong("total"), rs.getLong("paid_total"), rs.getBoolean("alert_flag"), instant(rs, "cancelled_at"),
            rs.getObject("cancelled_by", UUID.class), rs.getString("cancel_reason"), rs.getString("patient_name"),
            rs.getString("patient_file_number"), rs.getString("doctor_name"), rs.getString("practice_name"),
            rs.getString("practice_address"), rs.getString("practice_phone"), rs.getString("practice_tax_id"),
            rs.getString("invoice_footer"), instant(rs, "created_at"), rs.getObject("created_by", UUID.class),
            instant(rs, "updated_at"), rs.getObject("stamp_id", UUID.class));

    static final RowMapper<LineRow> LINE = (rs, i) -> new LineRow(rs.getObject("id", UUID.class),
            rs.getInt("position"), rs.getObject("item_id", UUID.class), rs.getString("label"), rs.getInt("quantity"),
            rs.getLong("unit_price"), rs.getLong("line_total"));

    static final RowMapper<PaymentRow> PAYMENT = (rs, i) -> new PaymentRow(rs.getObject("id", UUID.class),
            rs.getObject("invoice_id", UUID.class), PaymentMethod.valueOf(rs.getString("method")),
            rs.getLong("amount"), instant(rs, "paid_at"), rs.getString("reference"), rs.getLong("balance_after"),
            rs.getObject("recorded_by", UUID.class), rs.getObject("client_request_id", UUID.class),
            (Long) rs.getObject("provider_amount"), rs.getString("provider_currency"),
            rs.getString("conversion_rule"), rs.getString("stripe_session_id"),
            rs.getString("stripe_payment_intent_id"), rs.getObject("checkout_attempt_id", UUID.class),
            instant(rs, "created_at"), rs.getObject("correction_id", UUID.class), instant(rs, "corrected_at"),
            rs.getObject("corrected_by", UUID.class), rs.getString("correction_reason"),
            rs.getObject("stamp_id", UUID.class));

    static final RowMapper<AttemptRow> ATTEMPT = (rs, i) -> new AttemptRow(rs.getObject("id", UUID.class),
            rs.getObject("invoice_id", UUID.class), AttemptStatus.valueOf(rs.getString("status")),
            rs.getLong("expected_amount"), rs.getLong("expected_provider_amount"), instant(rs, "created_at"),
            instant(rs, "send_deadline"), instant(rs, "expires_at"), rs.getInt("sends_started"),
            rs.getInt("sends_answered"), rs.getBoolean("all_answers_rejected"), rs.getString("last_send_outcome"),
            rs.getString("stripe_session_id"), instant(rs, "stripe_created_at"), rs.getString("checkout_url"),
            rs.getBoolean("credited"),
            rs.getString("closed_by") == null ? null : ClosedBy.valueOf(rs.getString("closed_by")),
            instant(rs, "updated_at"));

    static final RowMapper<AlertRow> ALERT = (rs, i) -> new AlertRow(rs.getObject("id", UUID.class),
            AlertType.valueOf(rs.getString("type")), rs.getObject("invoice_id", UUID.class),
            rs.getObject("attempt_id", UUID.class), rs.getString("event_id"), instant(rs, "created_at"),
            rs.getObject("resolved_by", UUID.class), instant(rs, "resolved_at"), rs.getString("resolution_note"));

    @Autowired
    private JdbcTemplate jdbc;

    // ---------------------------------------------------------------- invoices

    public Optional<InvoiceRow> findInvoice(UUID id) {
        return jdbc.query("SELECT " + INVOICE_COLUMNS + " FROM invoice i WHERE i.id = ?", INVOICE, id).stream()
                .findFirst();
    }

    public InvoiceRow requireInvoice(UUID id) {
        return findInvoice(id).orElseThrow(() -> ApiException.notFound("Invoice"));
    }

    /** Locks the invoice row (lock order position 2) and returns its current state. */
    @Transactional(propagation = Propagation.MANDATORY)
    public InvoiceRow lockInvoice(UUID id) {
        return jdbc.query("SELECT " + INVOICE_COLUMNS + " FROM invoice i WHERE i.id = ? FOR UPDATE", INVOICE, id)
                .stream().findFirst().orElseThrow(() -> ApiException.notFound("Invoice"));
    }

    public List<LineRow> lines(UUID invoiceId) {
        return jdbc.query("""
                SELECT id, position, item_id, label, quantity, unit_price, line_total
                  FROM invoice_line WHERE invoice_id = ? ORDER BY position
                """, LINE, invoiceId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void event(UUID invoiceId, InvoiceEventType type, UUID actorId, UUID relatedId, Instant at) {
        jdbc.update("""
                INSERT INTO invoice_event (invoice_id, type, actor_id, occurred_at, related_id) VALUES (?, ?, ?, ?, ?)
                """, invoiceId, type.name(), actorId, Timestamp.from(at), relatedId);
    }

    // ---------------------------------------------------------------- payments

    public List<PaymentRow> payments(UUID invoiceId) {
        return jdbc.query("SELECT " + PAYMENT_COLUMNS + """
                 FROM payment p LEFT JOIN payment_correction c ON c.payment_id = p.id
                WHERE p.invoice_id = ? ORDER BY p.paid_at, p.created_at, p.id
                """, PAYMENT, invoiceId);
    }

    public Optional<PaymentRow> findPayment(UUID id) {
        return jdbc.query("SELECT " + PAYMENT_COLUMNS + """
                 FROM payment p LEFT JOIN payment_correction c ON c.payment_id = p.id WHERE p.id = ?
                """, PAYMENT, id).stream().findFirst();
    }

    public Optional<PaymentRow> findPaymentByRequest(UUID invoiceId, UUID clientRequestId) {
        return jdbc.query("SELECT " + PAYMENT_COLUMNS + """
                 FROM payment p LEFT JOIN payment_correction c ON c.payment_id = p.id
                WHERE p.invoice_id = ? AND p.client_request_id = ?
                """, PAYMENT, invoiceId, clientRequestId).stream().findFirst();
    }

    // ---------------------------------------------------------------- checkout attempts

    public Optional<AttemptRow> findAttempt(UUID id) {
        return jdbc.query("SELECT " + ATTEMPT_COLUMNS + " FROM stripe_checkout_session WHERE id = ?", ATTEMPT, id)
                .stream().findFirst();
    }

    public Optional<AttemptRow> findAttemptBySession(String stripeSessionId) {
        return jdbc.query("SELECT " + ATTEMPT_COLUMNS + " FROM stripe_checkout_session WHERE stripe_session_id = ?",
                ATTEMPT, stripeSessionId).stream().findFirst();
    }

    /** The attempt of the invoice that is not final yet (at most one, partial unique index). */
    public Optional<AttemptRow> nonFinalAttempt(UUID invoiceId) {
        return jdbc.query("SELECT " + ATTEMPT_COLUMNS + """
                 FROM stripe_checkout_session WHERE invoice_id = ? AND status IN ('CREATING', 'OPEN', 'EXPIRING')
                """, ATTEMPT, invoiceId).stream().findFirst();
    }

    public List<AttemptRow> attempts(UUID invoiceId) {
        return jdbc.query("SELECT " + ATTEMPT_COLUMNS
                + " FROM stripe_checkout_session WHERE invoice_id = ? ORDER BY created_at, id", ATTEMPT, invoiceId);
    }

    /** Locks one attempt (lock order position 3; the invoice must already be locked). */
    @Transactional(propagation = Propagation.MANDATORY)
    public AttemptRow lockAttempt(UUID id) {
        return jdbc.query("SELECT " + ATTEMPT_COLUMNS + " FROM stripe_checkout_session WHERE id = ? FOR UPDATE",
                ATTEMPT, id).stream().findFirst().orElseThrow(() -> new IllegalStateException("attempt vanished"));
    }

    // ---------------------------------------------------------------- alerts

    public List<AlertRow> alerts(UUID invoiceId) {
        return jdbc.query("SELECT " + ALERT_COLUMNS + " FROM billing_alert WHERE invoice_id = ? ORDER BY created_at",
                ALERT, invoiceId);
    }

    public Optional<AlertRow> findAlert(UUID id) {
        return jdbc.query("SELECT " + ALERT_COLUMNS + " FROM billing_alert WHERE id = ?", ALERT, id).stream()
                .findFirst();
    }

    /**
     * Raises an alert. When it is linked to an invoice (whose row the caller has locked) the invoice gets
     * {@code alert_flag}, which blocks desk payments, cancellation and new Checkout attempts until an admin resolves
     * every alert of the invoice (plan §9.8).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID raiseAlert(AlertType type, UUID invoiceId, UUID attemptId, String eventId, Instant now) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO billing_alert (id, type, invoice_id, attempt_id, event_id, created_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """, id, type.name(), invoiceId, attemptId, eventId, Timestamp.from(now));
        if (invoiceId != null) {
            jdbc.update("UPDATE invoice SET alert_flag = TRUE, updated_at = ? WHERE id = ? AND NOT alert_flag",
                    Timestamp.from(now), invoiceId);
            event(invoiceId, InvoiceEventType.ALERT_RAISED, null, id, now);
        }
        return id;
    }

    public boolean hasUnresolvedAlert(UUID invoiceId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM billing_alert WHERE invoice_id = ? AND resolved_at IS NULL)",
                Boolean.class, invoiceId));
    }

    static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp ts = rs.getTimestamp(column);
        return ts == null ? null : ts.toInstant();
    }
}
