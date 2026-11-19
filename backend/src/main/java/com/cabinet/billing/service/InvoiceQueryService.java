package com.cabinet.billing.service;

import com.cabinet.billing.api.BillingDtos.AlertView;
import com.cabinet.billing.api.BillingDtos.CheckoutResponse;
import com.cabinet.billing.api.BillingDtos.DoctorRef;
import com.cabinet.billing.api.BillingDtos.InvoiceDetail;
import com.cabinet.billing.api.BillingDtos.InvoiceListItem;
import com.cabinet.billing.api.BillingDtos.PatientInvoiceListItem;
import com.cabinet.billing.api.BillingDtos.PatientInvoiceView;
import com.cabinet.billing.domain.BillingEnums.InvoiceStatus;
import com.cabinet.billing.domain.BillingEnums.OnlinePaymentUnavailableReason;
import com.cabinet.billing.domain.BillingEnums.PaymentState;
import com.cabinet.billing.domain.BillingRows.InvoiceRow;
import com.cabinet.billing.domain.BillingRows.PaymentRow;
import com.cabinet.billing.domain.Money;
import com.cabinet.billing.pdf.BillingPdfService;
import com.cabinet.common.exception.ApiException;
import com.cabinet.common.security.Role;
import com.cabinet.patient.domain.Patient;
import com.cabinet.patient.service.PatientSelfService;
import com.cabinet.scheduling.api.AppointmentViews.PatientRef;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Invoice access (approved plan §4): secretaries see every invoice with its details; each patient sees their own
 * issued invoices (never drafts; another patient's invoice is 404, existence not revealed; 409
 * {@code PATIENT_PROFILE_PENDING} while their account is pending). Admins and doctors have no invoice access.
 */
@Service
public class InvoiceQueryService {

    private final BillingStore store;
    private final BillingAdminService admin;
    private final CheckoutService checkout;
    private final BillingPdfService pdf;
    private final PatientSelfService patients;
    private final JdbcTemplate jdbc;

    public InvoiceQueryService(BillingStore store, BillingAdminService admin, CheckoutService checkout,
                               BillingPdfService pdf, PatientSelfService patients, JdbcTemplate jdbc) {
        this.store = store;
        this.admin = admin;
        this.checkout = checkout;
        this.pdf = pdf;
        this.patients = patients;
        this.jdbc = jdbc;
    }

    public record Pdf(String filename, byte[] content) {
    }

    // ---------------------------------------------------------------- secretary

    @Transactional(readOnly = true)
    public Page<InvoiceListItem> search(InvoiceStatus status, PaymentState paymentState, UUID patientId,
                                        LocalDate from, LocalDate to, Boolean alert, int page, int size) {
        BillingAccess.require(Role.SECRETARY);
        StringBuilder where = new StringBuilder(" WHERE TRUE");
        List<Object> args = new ArrayList<>();
        if (status != null) {
            where.append(" AND i.status = ?");
            args.add(status.name());
        }
        if (paymentState != null) {
            where.append(switch (paymentState) {
                case UNPAID -> " AND i.paid_total = 0 AND i.status <> 'PAID'";
                case PARTIALLY_PAID -> " AND i.paid_total > 0 AND i.paid_total < i.total";
                case PAID -> " AND i.status = 'PAID'";
            });
        }
        if (patientId != null) {
            where.append(" AND i.patient_id = ?");
            args.add(patientId);
        }
        if (from != null) {
            where.append(" AND i.service_date >= ?");
            args.add(from);
        }
        if (to != null) {
            where.append(" AND i.service_date <= ?");
            args.add(to);
        }
        if (alert != null) {
            where.append(" AND i.alert_flag = ?");
            args.add(alert);
        }
        long total = jdbc.queryForObject("SELECT count(*) FROM invoice i" + where, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(size);
        pageArgs.add((long) page * size);
        List<InvoiceListItem> rows = jdbc.query("SELECT " + BillingStore.INVOICE_COLUMNS
                        + ", p.file_number AS live_file_number, p.first_name AS live_first_name,"
                        + " p.last_name AS live_last_name FROM invoice i JOIN patient p ON p.id = i.patient_id" + where
                        + " ORDER BY i.created_at DESC, i.id DESC LIMIT ? OFFSET ?",
                (rs, n) -> {
                    InvoiceRow inv = BillingStore.INVOICE.mapRow(rs, n);
                    PatientRef patient = new PatientRef(inv.patientId(), rs.getString("live_file_number"),
                            rs.getString("live_first_name"), rs.getString("live_last_name"));
                    return new InvoiceListItem(inv.id(), inv.number(), inv.status(), inv.paymentState(),
                            inv.serviceDate(), inv.issuedAt(), patient, inv.currency(), Money.formatTnd(inv.total()),
                            Money.formatTnd(inv.paidTotal()), Money.formatTnd(inv.balance()), inv.alertFlag(),
                            inv.createdAt());
                }, pageArgs.toArray());
        return new PageImpl<>(rows, PageRequest.of(page, size), total);
    }

    @Transactional(readOnly = true)
    public InvoiceDetail detail(UUID id) {
        BillingAccess.require(Role.SECRETARY);
        InvoiceRow inv = store.requireInvoice(id);
        Map<String, Object> patient = jdbc.queryForMap(
                "SELECT file_number, first_name, last_name FROM patient WHERE id = ?", inv.patientId());
        String doctorName = inv.doctorName() != null ? inv.doctorName() : jdbc.queryForObject(
                "SELECT first_name || ' ' || last_name FROM users WHERE id = ?", String.class, inv.doctorId());
        List<AlertView> alerts = store.alerts(id).stream().map(admin::alertView).toList();
        return new InvoiceDetail(inv.id(), inv.number(), inv.status(), inv.paymentState(), inv.appointmentId(),
                inv.serviceDate(), inv.issuedAt(),
                new PatientRef(inv.patientId(), (String) patient.get("file_number"),
                        (String) patient.get("first_name"), (String) patient.get("last_name")),
                new DoctorRef(inv.doctorId(), doctorName), inv.currency(), Money.formatTnd(inv.total()),
                Money.formatTnd(inv.paidTotal()), Money.formatTnd(inv.balance()), inv.alertFlag(), inv.cancelledAt(),
                inv.cancelReason(), store.lines(id).stream().map(BillingViews::line).toList(),
                store.payments(id).stream().map(BillingViews::payment).toList(),
                store.attempts(id).stream().map(BillingViews::attempt).toList(), alerts, inv.createdAt());
    }

    @Transactional(readOnly = true)
    public Pdf invoicePdf(UUID id) {
        BillingAccess.require(Role.SECRETARY);
        InvoiceRow inv = store.requireInvoice(id);
        return new Pdf(filename(inv), pdf.invoice(inv, store.lines(id), draftHeader(inv)));
    }

    @Transactional(readOnly = true)
    public Pdf receiptPdf(UUID paymentId) {
        BillingAccess.require(Role.SECRETARY);
        PaymentRow payment = store.findPayment(paymentId).orElseThrow(() -> ApiException.notFound("Payment"));
        InvoiceRow inv = store.requireInvoice(payment.invoiceId());
        return new Pdf("recu-" + inv.number() + "-" + paymentId.toString().substring(0, 8) + ".pdf",
                pdf.receipt(payment, inv));
    }

    /** Drafts have no snapshot yet: the PDF shows the live names under a "BROUILLON" watermark. */
    private BillingPdfService.DraftHeader draftHeader(InvoiceRow inv) {
        if (inv.wasIssued()) {
            return null;
        }
        Map<String, Object> p = jdbc.queryForMap(
                "SELECT file_number, first_name || ' ' || last_name AS name FROM patient WHERE id = ?",
                inv.patientId());
        String doctor = jdbc.queryForObject("SELECT first_name || ' ' || last_name FROM users WHERE id = ?",
                String.class, inv.doctorId());
        Map<String, String> settings = new java.util.HashMap<>();
        jdbc.query("SELECT key, value FROM system_setting", rs -> {
            settings.put(rs.getString("key"), rs.getString("value"));
        });
        return new BillingPdfService.DraftHeader((String) p.get("name"), (String) p.get("file_number"), doctor,
                settings.get("practice_name"), settings.get("practice_address"), settings.get("practice_phone"),
                settings.get("practice_tax_id"), settings.get("invoice_footer"));
    }

    private static String filename(InvoiceRow inv) {
        return inv.wasIssued() ? "facture-" + inv.number() + ".pdf"
                : "facture-brouillon-" + inv.id().toString().substring(0, 8) + ".pdf";
    }

    // ---------------------------------------------------------------- patient (own invoices only)

    @Transactional(readOnly = true)
    public List<PatientInvoiceListItem> patientInvoices() {
        UUID patientId = ownPatientId();
        return jdbc.query("SELECT " + BillingStore.INVOICE_COLUMNS
                        + " FROM invoice i WHERE i.patient_id = ? AND i.number IS NOT NULL ORDER BY i.issued_at DESC",
                BillingStore.INVOICE, patientId).stream()
                .map(inv -> new PatientInvoiceListItem(inv.id(), inv.number(), inv.status(), inv.paymentState(),
                        inv.serviceDate(), inv.issuedAt(), inv.currency(), Money.formatTnd(inv.total()),
                        Money.formatTnd(inv.balance()), store.nonFinalAttempt(inv.id()).isPresent()))
                .toList();
    }

    @Transactional(readOnly = true)
    public PatientInvoiceView patientInvoice(UUID id) {
        InvoiceRow inv = ownInvoice(id);
        boolean issued = inv.status() == InvoiceStatus.ISSUED;
        Optional<OnlinePaymentUnavailableReason> reason = issued ? CheckoutService.unavailableReason(inv)
                : Optional.empty();
        return new PatientInvoiceView(inv.id(), inv.number(), inv.status(), inv.paymentState(), inv.serviceDate(),
                inv.issuedAt(), inv.doctorName(), inv.currency(), Money.formatTnd(inv.total()),
                Money.formatTnd(inv.paidTotal()), Money.formatTnd(inv.balance()),
                store.lines(id).stream().map(BillingViews::line).toList(),
                store.payments(id).stream().map(BillingViews::patientPayment).toList(),
                issued && reason.isEmpty(), reason.orElse(null), store.nonFinalAttempt(id).isPresent(),
                inv.cancelledAt());
    }

    @Transactional(readOnly = true)
    public Pdf patientInvoicePdf(UUID id) {
        InvoiceRow inv = ownInvoice(id);
        return new Pdf(filename(inv), pdf.invoice(inv, store.lines(id), null));
    }

    @Transactional(readOnly = true)
    public Pdf patientReceiptPdf(UUID paymentId) {
        UUID patientId = ownPatientId();
        PaymentRow payment = store.findPayment(paymentId).orElseThrow(() -> ApiException.notFound("Payment"));
        InvoiceRow inv = store.requireInvoice(payment.invoiceId());
        if (!inv.patientId().equals(patientId)) {
            throw ApiException.notFound("Payment");
        }
        return new Pdf("recu-" + inv.number() + "-" + paymentId.toString().substring(0, 8) + ".pdf",
                pdf.receipt(payment, inv));
    }

    /** Starts (or reuses) the Stripe Checkout Session of one of the patient's own issued invoices. */
    public CheckoutResponse checkout(UUID invoiceId) {
        ownInvoice(invoiceId);
        return new CheckoutResponse(checkout.startCheckout(invoiceId,
                com.cabinet.common.security.CurrentUser.require().id()));
    }

    private UUID ownPatientId() {
        BillingAccess.require(Role.PATIENT);
        Patient patient = patients.requireOwnPatient();
        return patient.getId();
    }

    /** The patient's own invoice that has been issued; anything else is 404 (existence is not revealed). */
    private InvoiceRow ownInvoice(UUID id) {
        UUID patientId = ownPatientId();
        return store.findInvoice(id).filter(inv -> inv.patientId().equals(patientId) && inv.wasIssued())
                .orElseThrow(() -> ApiException.notFound("Invoice"));
    }

}
