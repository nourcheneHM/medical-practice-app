package com.cabinet.billing.service;

import com.cabinet.audit.AuditAction;
import com.cabinet.audit.AuditService;
import com.cabinet.billing.api.BillingDtos.DeskPaymentRequest;
import com.cabinet.billing.api.BillingDtos.PaymentView;
import com.cabinet.billing.domain.BillingEnums.InvoiceEventType;
import com.cabinet.billing.domain.BillingEnums.InvoiceStatus;
import com.cabinet.billing.domain.BillingRows.InvoiceRow;
import com.cabinet.billing.domain.BillingRows.PaymentRow;
import com.cabinet.billing.domain.Money;
import com.cabinet.common.exception.ApiException;
import com.cabinet.common.exception.ErrorCode;
import com.cabinet.common.security.Role;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Desk payments recorded by secretaries (approved plan §7): cash, cheque, card terminal, bank transfer; partial and
 * multiple; never above the balance (checked under the invoice lock, and by a CHECK); idempotent per
 * {@code Idempotency-Key}. Before recording, every online attempt of the invoice must be proven closed and no payment
 * alert may be unresolved.
 */
@Service
public class DeskPaymentService {

    static final String AUDIT_TARGET = "PAYMENT";
    /** 13 to 19 digits, possibly separated by spaces or dashes: what a card number looks like. */
    private static final Pattern DIGIT_RUN = Pattern.compile("\\d(?:[ -]?\\d){12,18}");

    private final BillingStore store;
    private final CheckoutService checkout;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final ZoneId zone;

    public DeskPaymentService(BillingStore store, CheckoutService checkout, AuditService audit, JdbcTemplate jdbc,
                              TransactionTemplate tx, Clock clock, ZoneId practiceZone) {
        this.store = store;
        this.checkout = checkout;
        this.audit = audit;
        this.jdbc = jdbc;
        this.tx = tx;
        this.clock = clock;
        this.zone = practiceZone;
    }

    public record Recorded(PaymentView payment, boolean created) {
    }

    public Recorded record(UUID invoiceId, String idempotencyKey, DeskPaymentRequest request) {
        UUID by = BillingAccess.require(Role.SECRETARY).id();
        UUID requestId = parseKey(idempotencyKey);
        InvoiceRow current = store.requireInvoice(invoiceId);
        Optional<PaymentRow> replay = store.findPaymentByRequest(invoiceId, requestId);
        if (replay.isPresent()) {
            return new Recorded(BillingViews.payment(replay.get()), false);
        }
        if (!request.method().isDesk()) {
            throw ApiException.fieldError("method", "must be CASH, CHEQUE, CARD_TERMINAL or BANK_TRANSFER");
        }
        long amount = Money.parseTnd(request.amount(), "amount");
        String reference = cleanReference(request.reference());
        Instant now = clock.instant();
        Instant paidAt = request.paidAt() == null ? now : request.paidAt().toInstant();
        if (paidAt.isAfter(now)) {
            throw ApiException.fieldError("paidAt", "must not be in the future");
        }
        checkPayable(current, amount, paidAt);
        checkout.closeAllAttempts(invoiceId);
        return tx.execute(status -> {
            InvoiceRow invoice = store.lockInvoice(invoiceId);
            Optional<PaymentRow> concurrent = store.findPaymentByRequest(invoiceId, requestId);
            if (concurrent.isPresent()) {
                return new Recorded(BillingViews.payment(concurrent.get()), false);
            }
            checkPayable(invoice, amount, paidAt);
            if (store.nonFinalAttempt(invoiceId).isPresent()) {
                throw CheckoutService.inProgress(CheckoutService.RETRY_CONFLICT_SECONDS);
            }
            UUID paymentId = UUID.randomUUID();
            long paidTotal = invoice.paidTotal() + amount;
            long balanceAfter = invoice.total() - paidTotal;
            jdbc.update("""
                    INSERT INTO payment (id, invoice_id, method, amount, currency, paid_at, reference, balance_after,
                                         recorded_by, client_request_id, created_at)
                    VALUES (?, ?, ?, ?, 'TND', ?, ?, ?, ?, ?, ?)
                    """, paymentId, invoiceId, request.method().name(), amount, Timestamp.from(paidAt), reference,
                    balanceAfter, by, requestId, Timestamp.from(now));
            jdbc.update("""
                    UPDATE invoice SET paid_total = ?, status = ?, updated_at = ?, updated_by = ?, version = version + 1
                     WHERE id = ?
                    """, paidTotal, balanceAfter == 0 ? InvoiceStatus.PAID.name() : InvoiceStatus.ISSUED.name(),
                    Timestamp.from(now), by, invoiceId);
            store.event(invoiceId, InvoiceEventType.PAYMENT_RECORDED, by, paymentId, now);
            if (balanceAfter == 0) {
                store.event(invoiceId, InvoiceEventType.PAID, by, paymentId, now);
            }
            audit.record(AuditAction.RECORD_PAYMENT, AUDIT_TARGET, paymentId);
            return new Recorded(BillingViews.payment(store.findPayment(paymentId).orElseThrow()), true);
        });
    }

    private void checkPayable(InvoiceRow invoice, long amount, Instant paidAt) {
        if (invoice.status() != InvoiceStatus.ISSUED) {
            throw ApiException.conflict(ErrorCode.INVALID_INVOICE_STATUS,
                    "Payments can only be recorded on an issued invoice with a balance.");
        }
        if (invoice.alertFlag()) {
            throw CheckoutService.alertUnresolved();
        }
        if (amount > invoice.balance()) {
            throw ApiException.conflict(ErrorCode.AMOUNT_EXCEEDS_BALANCE, "The amount exceeds the invoice balance.")
                    .with("balance", Money.formatTnd(invoice.balance()));
        }
        if (paidAt.atZone(zone).toLocalDate().isBefore(invoice.issuedAt().atZone(zone).toLocalDate())) {
            throw ApiException.fieldError("paidAt", "must not be before the issue date of the invoice");
        }
    }

    private static UUID parseKey(String key) {
        if (key == null || key.isBlank()) {
            throw ApiException.fieldError("Idempotency-Key", "header is required (a UUID)");
        }
        try {
            return UUID.fromString(key.strip());
        } catch (IllegalArgumentException e) {
            throw ApiException.fieldError("Idempotency-Key", "must be a UUID");
        }
    }

    /** The reference must never hold a card number (13-19 digits passing the Luhn check). */
    static String cleanReference(String reference) {
        if (reference == null || reference.isBlank()) {
            return null;
        }
        Matcher m = DIGIT_RUN.matcher(reference);
        while (m.find()) {
            String digits = m.group().replaceAll("[ -]", "");
            if (digits.length() >= 13 && digits.length() <= 19 && luhn(digits)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.CARD_NUMBER_NOT_ALLOWED,
                        "Card numbers must never be entered.",
                        List.of(Map.of("field", "reference", "message", "looks like a card number")));
            }
        }
        return reference.strip();
    }

    static boolean luhn(String digits) {
        int sum = 0;
        boolean twice = false;
        for (int i = digits.length() - 1; i >= 0; i--) {
            int d = digits.charAt(i) - '0';
            if (twice) {
                d *= 2;
                if (d > 9) {
                    d -= 9;
                }
            }
            sum += d;
            twice = !twice;
        }
        return sum % 10 == 0;
    }
}
